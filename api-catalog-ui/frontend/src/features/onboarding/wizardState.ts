/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { findMethod, methodById, reviewStepIndex } from './methods';
import type { CategoryConfig, FieldConfig, FieldValue, MethodId, OnboardingMethod } from './methods';
import { isDependencySatisfied } from './yamlOutput';
import type { SetValues } from './yamlOutput';
import type { ImportOutcome } from './yamlImport';

/**
 * Wizard state (brief §5 "Wizard acceptance" 2 and 3).
 *
 * The state belongs to the wizard screen only — a scored reducer owned by the onboarding route,
 * never a global store. Values are kept per category and per repeatable set so that moving Back
 * and forward never loses an edit.
 */
export interface FieldIssue {
    category: string;
    field: string;
    setIndex: number;
    /** Step index the issue belongs to (so review can offer a correction jump). */
    stepIndex: number;
    label: string;
    message: string;
}

export interface UnsupportedField {
    path: string;
    message: string;
}

export interface ImportReport {
    fileName: string;
    unsupported: UnsupportedField[];
}

export type AuthorizationState = 'unknown' | 'checking' | 'granted' | 'denied' | 'failed';

export type SaveOutcome =
    | { kind: 'idle' }
    | { kind: 'saving' }
    | { kind: 'saved'; serviceId: string }
    | { kind: 'conflict'; serviceId: string; yaml: string }
    | { kind: 'error'; message: string }
    | { kind: 'permission'; message: string };

export interface UnresolvedPlaceholder {
    category: string;
    field: string;
    setIndex: number;
    token: string;
}

export interface WizardState {
    methodId: MethodId | null;
    /** 0 = method step; 1..navCount = field steps; last = review. */
    stepIndex: number;
    sets: Record<string, SetValues[]>;
    touched: Record<string, boolean>;
    /** True once Continue was attempted on a step with problems, so all its errors show. */
    stepAttempted: boolean;
    importReport: ImportReport | null;
    importError: string | null;
    authorization: AuthorizationState;
    saveOutcome: SaveOutcome;
}

export type WizardAction =
    | { type: 'select-method'; methodId: MethodId }
    | { type: 'edit-field'; category: string; setIndex: number; field: string; value: FieldValue }
    | { type: 'add-set'; category: string }
    | { type: 'remove-set'; category: string; setIndex: number }
    | { type: 'continue' }
    | { type: 'back' }
    | { type: 'go-to'; stepIndex: number }
    | { type: 'import-result'; fileName: string; outcome: ImportOutcome }
    | { type: 'import-error'; message: string }
    | { type: 'authorization'; state: AuthorizationState }
    | { type: 'save-outcome'; outcome: SaveOutcome }
    | { type: 'dismiss-conflict' };

export function initialState(): WizardState {
    return {
        methodId: null,
        stepIndex: 0,
        sets: {},
        touched: {},
        stepAttempted: false,
        importReport: null,
        importError: null,
        authorization: 'unknown',
        saveOutcome: { kind: 'idle' },
    };
}

export function templateValues(category: CategoryConfig): SetValues {
    const values: SetValues = {};
    Object.keys(category.template).forEach((key) => {
        values[key] = category.template[key].value;
    });
    return values;
}

export function defaultSetsFor(method: OnboardingMethod): Record<string, SetValues[]> {
    const sets: Record<string, SetValues[]> = {};
    method.categories.forEach((category) => {
        sets[category.text] = [templateValues(category)];
    });
    return sets;
}

function categoryOf(method: OnboardingMethod, text: string): CategoryConfig | undefined {
    return method.categories.find((category) => category.text === text);
}

function categoryStepIndex(method: OnboardingMethod, category: CategoryConfig): number {
    return 1 + method.navOrder.indexOf(category.nav);
}

export function touchedFieldKey(category: string, setIndex: number, field: string): string {
    return `${category}\u0000${setIndex}\u0000${field}`;
}

export function markTouched(
    touched: Record<string, boolean>,
    category: string,
    setIndex: number,
    field: string
): Record<string, boolean> {
    return { ...touched, [touchedFieldKey(category, setIndex, field)]: true };
}

/**
 * Fields the form renders for one set: fixed defaults (`hide`) are not editable and fields whose
 * dependency is not met stay out of the form.
 */
export function visibleFields(category: CategoryConfig, values: SetValues): FieldConfig[] {
    return Object.keys(category.template)
        .map((key) => category.template[key])
        .filter((field) => field.hide !== true && isDependencySatisfied(field, values));
}

/** Rewrite the fields of a minion category at the same index (Routes -> API Info gatewayUrl). */
function propagateMinions(
    sets: Record<string, SetValues[]>,
    category: CategoryConfig,
    setIndex: number,
    fieldKey: string
): Record<string, SetValues[]> {
    if (category.minions === undefined) {
        return sets;
    }
    let result = sets;
    Object.keys(category.minions).forEach((minionText) => {
        const fieldKeys = category.minions?.[minionText] ?? [];
        if (!fieldKeys.includes(fieldKey)) {
            return;
        }
        const minionSets = result[minionText];
        const sourceSets = result[category.text];
        if (minionSets === undefined || sourceSets === undefined || minionSets[setIndex] === undefined) {
            return;
        }
        const value = sourceSets[setIndex]?.[fieldKey];
        if (value === undefined) {
            return;
        }
        const updatedMinion = [...minionSets];
        updatedMinion[setIndex] = { ...updatedMinion[setIndex], [fieldKey]: value };
        result = { ...result, [minionText]: updatedMinion };
    });
    return result;
}

function restrictValue(field: FieldConfig, value: FieldValue): FieldValue {
    if (typeof value !== 'string') {
        return value;
    }
    let result = value;
    if (typeof field.maxLength === 'number' && result.length > field.maxLength) {
        result = result.substring(0, field.maxLength);
    }
    if (field.lowercase === true) {
        result = result.toLowerCase();
    }
    return result;
}

function applyEdit(state: WizardState, action: Extract<WizardAction, { type: 'edit-field' }>): WizardState {
    if (state.methodId === null) {
        return state;
    }
    const method = methodById(state.methodId);
    const category = categoryOf(method, action.category);
    if (category === undefined) {
        return state;
    }
    const field = category.template[action.field];
    if (field === undefined) {
        return state;
    }
    const current = state.sets[category.text] ?? [templateValues(category)];
    if (action.setIndex < 0 || action.setIndex >= current.length) {
        return state;
    }
    const value = restrictValue(field, action.value);
    const updated = [...current];
    updated[action.setIndex] = { ...updated[action.setIndex], [action.field]: value };
    let sets = { ...state.sets, [category.text]: updated };
    sets = propagateMinions(sets, category, action.setIndex, action.field);
    return {
        ...state,
        sets,
        touched: markTouched(state.touched, action.category, action.setIndex, action.field),
        saveOutcome: { kind: 'idle' },
    };
}

function applyAddSet(state: WizardState, categoryText: string): WizardState {
    if (state.methodId === null) {
        return state;
    }
    const method = methodById(state.methodId);
    const category = categoryOf(method, categoryText);
    if (category === undefined || !category.multiple) {
        return state;
    }
    const current = state.sets[category.text] ?? [templateValues(category)];
    const sets: Record<string, SetValues[]> = {
        ...state.sets,
        [category.text]: [...current, templateValues(category)],
    };
    if (category.minions !== undefined) {
        Object.keys(category.minions).forEach((minionText) => {
            const minion = categoryOf(method, minionText);
            if (minion === undefined) {
                return;
            }
            const minionSets = sets[minion.text] ?? [templateValues(minion)];
            sets[minion.text] = [...minionSets, templateValues(minion)];
        });
    }
    return { ...state, sets, saveOutcome: { kind: 'idle' } };
}

function applyRemoveSet(state: WizardState, categoryText: string, setIndex: number): WizardState {
    if (state.methodId === null || setIndex <= 0) {
        return state;
    }
    const method = methodById(state.methodId);
    const category = categoryOf(method, categoryText);
    if (category === undefined || !category.multiple) {
        return state;
    }
    const current = state.sets[category.text];
    if (current === undefined || setIndex >= current.length) {
        return state;
    }
    const sets: Record<string, SetValues[]> = {
        ...state.sets,
        [category.text]: current.filter((_, index) => index !== setIndex),
    };
    if (category.minions !== undefined) {
        Object.keys(category.minions).forEach((minionText) => {
            const minionSets = sets[minionText];
            if (minionSets !== undefined && setIndex < minionSets.length) {
                sets[minionText] = minionSets.filter((_, index) => index !== setIndex);
            }
        });
    }
    return { ...state, sets, saveOutcome: { kind: 'idle' } };
}

function validateSet(
    method: OnboardingMethod,
    category: CategoryConfig,
    setIndex: number,
    values: SetValues
): FieldIssue[] {
    const issues: FieldIssue[] = [];
    const stepIndex = categoryStepIndex(method, category);
    Object.keys(category.template).forEach((key) => {
        const field = category.template[key];
        if (field.hide === true || !isDependencySatisfied(field, values)) {
            return;
        }
        const value = values[key] === undefined ? field.value : values[key];
        const text = typeof value === 'string' ? value : String(value);
        if (typeof value !== 'boolean' && text.trim() === '') {
            if (field.optional !== true) {
                issues.push({
                    category: category.text,
                    field: key,
                    setIndex,
                    stepIndex,
                    label: field.question,
                    message: 'A value is required.',
                });
            }
            return;
        }
        if (field.regexRestriction !== undefined) {
            field.regexRestriction.forEach((restriction) => {
                if (!new RegExp(restriction.value).test(text)) {
                    issues.push({
                        category: category.text,
                        field: key,
                        setIndex,
                        stepIndex,
                        label: field.question,
                        message: restriction.tooltip,
                    });
                }
            });
        }
        if (field.validUrl === true) {
            try {
                // eslint-disable-next-line no-new
                new URL(text);
            } catch {
                issues.push({
                    category: category.text,
                    field: key,
                    setIndex,
                    stepIndex,
                    label: field.question,
                    message: 'The URL has to be valid, example: https://localhost:10014',
                });
            }
        }
    });
    return issues;
}

/** Problems of every field of one step. */
export function validateStep(state: WizardState): FieldIssue[] {
    if (state.methodId === null) {
        return [];
    }
    const method = methodById(state.methodId);
    const issues: FieldIssue[] = [];
    method.categories.forEach((category) => {
        if (categoryStepIndex(method, category) !== state.stepIndex) {
            return;
        }
        const sets = state.sets[category.text] ?? [templateValues(category)];
        sets.forEach((values, setIndex) => {
            issues.push(...validateSet(method, category, setIndex, values));
        });
    });
    return issues;
}

/** Problems of the whole wizard, for the review step. */
export function validateAll(state: WizardState): FieldIssue[] {
    if (state.methodId === null) {
        return [];
    }
    const method = methodById(state.methodId);
    const issues: FieldIssue[] = [];
    method.categories.forEach((category) => {
        const sets = state.sets[category.text] ?? [templateValues(category)];
        sets.forEach((values, setIndex) => {
            issues.push(...validateSet(method, category, setIndex, values));
        });
    });
    return issues;
}

export function isReviewStep(state: WizardState): boolean {
    if (state.methodId === null) {
        return false;
    }
    return state.stepIndex === reviewStepIndex(methodById(state.methodId));
}

export function serviceIdFor(state: WizardState): string {
    if (state.methodId === null) {
        return '';
    }
    const method = methodById(state.methodId);
    const category = method.categories.find((entry) => entry.template.serviceId !== undefined);
    if (category === undefined) {
        return '';
    }
    const value = state.sets[category.text]?.[0]?.serviceId;
    return typeof value === 'string' ? value.trim() : '';
}

function mergeImportedSets(
    method: OnboardingMethod,
    current: Record<string, SetValues[]>,
    imported: Record<string, SetValues[]>
): Record<string, SetValues[]> {
    let sets: Record<string, SetValues[]> = { ...current };
    method.categories.forEach((category) => {
        const categoryImport = imported[category.text];
        if (categoryImport === undefined) {
            return;
        }
        const existing = sets[category.text] ?? [templateValues(category)];
        const merged = existing.map((set) => ({ ...set }));
        categoryImport.forEach((importedSet, setIndex) => {
            while (merged.length <= setIndex) {
                merged.push({ ...merged[0] });
            }
            merged[setIndex] = { ...merged[setIndex], ...importedSet };
        });
        sets[category.text] = merged;
    });
    // Keep the minion fields consistent with the imported shared values.
    method.categories.forEach((category) => {
        if (category.minions === undefined) {
            return;
        }
        Object.keys(category.minions).forEach((minionText) => {
            (category.minions?.[minionText] ?? []).forEach((fieldKey) => {
                const sourceSets = sets[category.text] ?? [];
                sourceSets.forEach((sourceSet, setIndex) => {
                    if (sourceSet[fieldKey] === undefined) {
                        return;
                    }
                    const minionSets = sets[minionText];
                    if (minionSets === undefined || minionSets[setIndex] === undefined) {
                        return;
                    }
                    const updated = [...minionSets];
                    updated[setIndex] = { ...updated[setIndex], [fieldKey]: sourceSet[fieldKey] };
                    sets = { ...sets, [minionText]: updated };
                });
            });
        });
    });
    return sets;
}

/**
 * Resolve `${...}` placeholders against the values the wizard itself carries:
 * `${apiml.service.<field>}` reads the `apiml/service` fields (Spring), `${routes.<field>}`
 * reads a Routes category, and a plain `${<field>}` reads a field of that name in any category.
 * A placeholder with no non-empty source stays unresolved and is flagged before export; the
 * phrase is kept verbatim (it is the enabler's own placeholder syntax, never replaced by a demo
 * value).
 */
function availableValues(method: OnboardingMethod, sets: Record<string, SetValues[]>): Record<string, string> {
    const available: Record<string, string> = {};
    method.categories.forEach((category) => {
        const values = sets[category.text]?.[0] ?? {};
        const { indentation } = category;
        Object.keys(category.template).forEach((key) => {
            const value = values[key];
            if (value === undefined) {
                return;
            }
            const text = typeof value === 'string' ? value.trim() : String(value);
            if (text === '') {
                return;
            }
            available[key] = String(value);
            if (indentation === 'apiml/service') {
                available[`apiml.service.${key}`] = String(value);
            }
            if (indentation === 'routes' || (indentation ?? '').endsWith('/routes')) {
                available[`routes.${key}`] = String(value);
            }
            if (indentation === 'instance') {
                available[`instance.${key}`] = String(value);
            }
        });
    });
    return available;
}

function resolves(token: string, available: Record<string, string>, depth: number): boolean {
    if (depth > 8) {
        return false;
    }
    const value = available[token];
    if (value === undefined || value.trim() === '') {
        return false;
    }
    const nested = [...value.matchAll(/\$\{([^}]+)\}/g)].map((match) => match[1]);
    if (nested.length === 0) {
        return true;
    }
    return nested.every((inner) => resolves(inner, available, depth + 1));
}

export function findUnresolvedPlaceholders(state: WizardState): UnresolvedPlaceholder[] {
    if (state.methodId === null) {
        return [];
    }
    const method = methodById(state.methodId);
    const available = availableValues(method, state.sets);
    const result: UnresolvedPlaceholder[] = [];
    method.categories.forEach((category) => {
        (state.sets[category.text] ?? []).forEach((values, setIndex) => {
            Object.keys(category.template).forEach((key) => {
                const field = category.template[key];
                if (!isDependencySatisfied(field, values)) {
                    return;
                }
                const value = values[key];
                if (typeof value !== 'string' || !value.includes('${')) {
                    return;
                }
                const tokens = [...value.matchAll(/\$\{([^}]+)\}/g)].map((match) => match[1]);
                const seen = new Set<string>();
                tokens.forEach((token) => {
                    if (seen.has(token) || resolves(token, available, 0)) {
                        return;
                    }
                    seen.add(token);
                    result.push({ category: category.text, field: key, setIndex, token });
                });
            });
        });
    });
    return result;
}

function resetSave(state: WizardState, changes: Partial<WizardState>): WizardState {
    return { ...state, saveOutcome: { kind: 'idle' }, ...changes };
}

export function wizardReducer(state: WizardState, action: WizardAction): WizardState {
    switch (action.type) {
        case 'select-method': {
            if (state.methodId === action.methodId) {
                return state;
            }
            // A stale id from an older bundle or a restored draft is not offered any more: keep the
            // current state so the method step simply offers the methods that exist.
            const method = findMethod(action.methodId);
            if (method === undefined) {
                return state;
            }
            return resetSave(initialState(), {
                methodId: method.id,
                sets: defaultSetsFor(method),
            });
        }
        case 'edit-field':
            return applyEdit(state, action);
        case 'add-set':
            return applyAddSet(state, action.category);
        case 'remove-set':
            return applyRemoveSet(state, action.category, action.setIndex);
        case 'continue': {
            if (state.methodId === null) {
                return state;
            }
            const method = methodById(state.methodId);
            if (state.stepIndex >= reviewStepIndex(method)) {
                return state;
            }
            const issues = validateStep(state);
            if (issues.length > 0) {
                return { ...state, stepAttempted: true };
            }
            return { ...state, stepIndex: state.stepIndex + 1, stepAttempted: false };
        }
        case 'back':
            return state.stepIndex <= 0 ? state : { ...state, stepIndex: state.stepIndex - 1, stepAttempted: false };
        case 'go-to':
            return { ...state, stepIndex: action.stepIndex, stepAttempted: false };
        case 'import-result': {
            if (!action.outcome.ok) {
                return { ...state, importError: action.outcome.error };
            }
            if (state.methodId === null) {
                return state;
            }
            const method = methodById(state.methodId);
            return resetSave(state, {
                sets: mergeImportedSets(method, state.sets, action.outcome.sets),
                importError: null,
                importReport: { fileName: action.fileName, unsupported: action.outcome.unsupported },
            });
        }
        case 'import-error':
            return { ...state, importError: action.message };
        case 'authorization':
            return { ...state, authorization: action.state };
        case 'save-outcome':
            return { ...state, saveOutcome: action.outcome };
        case 'dismiss-conflict':
            return state.saveOutcome.kind === 'conflict' ? { ...state, saveOutcome: { kind: 'idle' } } : state;
        default:
            return state;
    }
}
