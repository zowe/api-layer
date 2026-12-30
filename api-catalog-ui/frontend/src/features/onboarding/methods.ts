/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { enablerData } from '../../components/Wizard/configs/wizard_onboarding_methods';
import { categoryData } from '../../components/Wizard/configs/wizard_categories';

/**
 * Onboarding methods (brief §5 "Wizard acceptance" 1, D6).
 *
 * The field definitions, dependencies, defaults, category order and navigation come from the
 * existing configuration in `src/components/Wizard/configs`; this module resolves them per method
 * and gives every method a stable `id`. The six methods of the base are kept in order; Micronaut
 * was removed from the product (D6) and is not re-added.
 */
export type MethodId = 'plain-java' | 'spring' | 'node-js' | 'python' | 'static-onboarding' | 'direct-eureka';

export type FieldValue = string | number | boolean;

export interface RegexRestriction {
    value: string;
    tooltip: string;
}

/** One input of a category, as the wizard renders and validates it. */
export interface FieldConfig {
    key: string;
    question: string;
    tooltip?: string;
    value: FieldValue;
    optional?: boolean;
    /** Hidden from the form but written to the generated configuration (a fixed default). */
    hide?: boolean;
    /** Visible and exported only while the referenced fields of the same set equal these values. */
    dependencies?: Record<string, string>;
    regexRestriction?: RegexRestriction[];
    validUrl?: boolean;
    options?: string[];
    maxLength?: number;
    lowercase?: boolean;
    type?: string;
}

/** A category of the wizard, with its method-specific overrides already applied. */
export interface CategoryConfig {
    /** Category key (`text` in the configuration); unique within a method. */
    text: string;
    /** Step (navigation group) the category belongs to. */
    nav: string;
    /** Default set of field values; repeated groups clone this template. */
    template: Record<string, FieldConfig>;
    multiple: boolean;
    noKey: boolean;
    inArr: boolean;
    indentation?: string;
    /** Minion categories whose listed fields mirror this category's fields at the same set index. */
    minions?: Record<string, string[]>;
    help?: string;
    helpUrl?: { title: string; link: string };
}

export interface OnboardingStep {
    key: string;
    label: string;
    /** Index of this step in the method's step list. */
    index: number;
}

export interface OnboardingMethod {
    id: MethodId;
    name: string;
    /** `direct-eureka` has no category list: it hands out instructions and a request example only. */
    kind: 'config' | 'direct-eureka';
    categories: CategoryConfig[];
    navOrder: string[];
    steps: OnboardingStep[];
}

export const METHOD_STEP_LABEL = 'Method';
export const REVIEW_STEP_LABEL = 'Review';

interface RawField {
    value?: FieldValue;
    question?: string;
    tooltip?: string;
    optional?: boolean;
    hide?: boolean;
    hidden?: boolean;
    show?: boolean;
    dependencies?: Record<string, string>;
    regexRestriction?: RegexRestriction[];
    validUrl?: boolean;
    options?: string[];
    maxLength?: number;
    lowercase?: boolean;
    type?: string;
    [key: string]: unknown;
}

type RawSet = Record<string, RawField>;

interface RawCategory {
    text: string;
    content?: RawSet | RawSet[];
    multiple?: boolean;
    noKey?: boolean;
    inArr?: boolean;
    indentation?: string;
    arrIndent?: string;
    minions?: Record<string, string[]>;
    help?: string;
    helpUrl?: { title: string; link: string };
}

interface RawCategoryInfo {
    name: string;
    nav?: string;
    indentation?: string;
    multiple?: boolean;
    inArr?: boolean;
    arrIndent?: string;
    minions?: Record<string, string[]>;
}

interface RawMethod {
    id: string;
    text: string;
    categories?: RawCategoryInfo[];
    defaults?: Record<string, Record<string, { value: FieldValue; hide?: boolean }>>;
}

const rawMethods = enablerData as unknown as RawMethod[];
const rawCategories = categoryData as unknown as RawCategory[];

/** Short, product-facing description shown next to each method on the method step. */
const METHOD_DESCRIPTIONS: Record<MethodId, string> = {
    'plain-java': 'Generate a configuration for the Plain Java enabler.',
    spring: 'Generate a configuration for the Spring enabler.',
    'node-js': 'Generate a configuration for the Node JS enabler.',
    python: 'Generate a configuration for the Python enabler.',
    'static-onboarding': 'Onboard a service with a static definition YAML.',
    'direct-eureka': 'Prepare the registration request for a direct call to the Discovery Service.',
};

function isRecord(value: unknown): value is Record<string, unknown> {
    return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function normalizeField(
    key: string,
    raw: RawField,
    defaults?: Record<string, { value: FieldValue; hide?: boolean }>
): FieldConfig {
    const baseValue: FieldValue = raw.value !== undefined ? raw.value : '';
    const field: FieldConfig = {
        key,
        question: typeof raw.question === 'string' ? raw.question : key,
        value: baseValue,
    };
    if (typeof raw.tooltip === 'string' && raw.tooltip !== '') {
        field.tooltip = raw.tooltip;
    }
    if (raw.optional === true) {
        field.optional = true;
    }
    if (raw.hide === true || raw.hidden === true) {
        field.hide = true;
    }
    if (isRecord(raw.dependencies)) {
        field.dependencies = { ...(raw.dependencies as Record<string, string>) };
    }
    if (Array.isArray(raw.regexRestriction)) {
        field.regexRestriction = raw.regexRestriction;
    }
    if (raw.validUrl === true) {
        field.validUrl = true;
    }
    if (Array.isArray(raw.options)) {
        field.options = raw.options;
    }
    if (typeof raw.maxLength === 'number') {
        field.maxLength = raw.maxLength;
    }
    if (raw.lowercase === true) {
        field.lowercase = true;
    }
    if (raw.type === 'password') {
        field.type = 'password';
    }
    // Method defaults override the configured value (and may hide a field the enabler fixes).
    const override = defaults?.[key];
    if (override !== undefined) {
        field.value = override.value;
        if (override.hide === true) {
            field.hide = true;
        }
    }
    return field;
}

function normalizeTemplate(
    raw: RawSet,
    defaults?: Record<string, { value: FieldValue; hide?: boolean }>
): Record<string, FieldConfig> {
    const result: Record<string, FieldConfig> = {};
    Object.keys(raw).forEach((key) => {
        const fieldRaw = raw[key];
        if (isRecord(fieldRaw)) {
            result[key] = normalizeField(key, fieldRaw as RawField, defaults);
        }
    });
    return result;
}

function buildCategory(method: RawMethod, info: RawCategoryInfo): CategoryConfig | null {
    const category = rawCategories.find((entry) => entry.text === info.name);
    if (category === undefined || category.content === undefined) {
        // A method may name a category the configuration does not define; it is skipped as before.
        return null;
    }
    const templateRaw = Array.isArray(category.content) ? category.content[0] : category.content;
    const template = normalizeTemplate(templateRaw ?? {}, method.defaults?.[info.name]);
    const resolved: CategoryConfig = {
        text: category.text,
        nav: info.nav ?? info.name,
        template,
        multiple: info.multiple ?? category.multiple ?? false,
        noKey: category.noKey === true,
        inArr: info.inArr ?? category.inArr ?? false,
    };
    const indentation = info.indentation ?? category.indentation;
    if (typeof indentation === 'string' && indentation !== '') {
        resolved.indentation = indentation;
    }
    const minions = info.minions ?? category.minions;
    if (minions !== undefined) {
        resolved.minions = { ...minions };
    }
    if (typeof category.help === 'string') {
        resolved.help = category.help;
    }
    if (category.helpUrl !== undefined) {
        resolved.helpUrl = category.helpUrl;
    }
    return resolved;
}

function buildSteps(categories: CategoryConfig[]): OnboardingStep[] {
    const navs: string[] = [];
    categories.forEach((category) => {
        if (!navs.includes(category.nav)) {
            navs.push(category.nav);
        }
    });
    const steps: OnboardingStep[] = [{ key: 'method', label: METHOD_STEP_LABEL, index: 0 }];
    navs.forEach((nav) => {
        steps.push({ key: `nav:${nav}`, label: nav, index: steps.length });
    });
    steps.push({ key: 'review', label: REVIEW_STEP_LABEL, index: steps.length });
    return steps;
}

function buildMethod(raw: RawMethod): OnboardingMethod {
    const id = raw.id as MethodId;
    const categories: CategoryConfig[] = [];
    (raw.categories ?? []).forEach((info) => {
        const category = buildCategory(raw, info);
        if (category !== null) {
            categories.push(category);
        }
    });
    const navOrder: string[] = [];
    categories.forEach((category) => {
        if (!navOrder.includes(category.nav)) {
            navOrder.push(category.nav);
        }
    });
    return {
        id,
        name: raw.text,
        kind: raw.categories === undefined ? 'direct-eureka' : 'config',
        categories,
        navOrder,
        steps: buildSteps(categories),
    };
}

export const ONBOARDING_METHODS: readonly OnboardingMethod[] = rawMethods.map(buildMethod);

export const ONBOARDING_METHOD_IDS: readonly MethodId[] = ONBOARDING_METHODS.map((method) => method.id);

export function methodById(id: MethodId): OnboardingMethod {
    const method = ONBOARDING_METHODS.find((entry) => entry.id === id);
    if (method === undefined) {
        throw new Error(`Unknown onboarding method: ${id}`);
    }
    return method;
}

export function methodDescription(method: OnboardingMethod): string {
    return METHOD_DESCRIPTIONS[method.id];
}

/** Index of the review step for a method (the last step). */
export function reviewStepIndex(method: OnboardingMethod): number {
    return method.steps.length - 1;
}

/**
 * Direct Call to Eureka: the method has no category list on the base. Its handoff stays
 * documentation only — the wizard never sends a registration request to the Discovery Service.
 */
export const DIRECT_EUREKA_INSTRUCTIONS =
    'Send a POST request to the Discovery Service at <discovery-service-url>/apps/<serviceId> with an ' +
    'application/json body that describes the instance. The API Catalog does not send this request; ' +
    'review the example and send it from your own tooling. Replace every value written as <...> with the ' +
    'values for your service.';

export const DIRECT_EUREKA_REQUEST_EXAMPLE = JSON.stringify(
    {
        instance: {
            instanceId: '<hostname>:<serviceId>:<port>',
            app: '<serviceId>',
            hostName: '<hostname>',
            ipAddr: '<ip-address>',
            vipAddress: '<serviceId>',
            status: 'UP',
            port: { $: '<port>', '@enabled': false },
            securePort: { $: '<port>', '@enabled': true },
            homePageUrl: '<https://hostname:port/service-path>',
            statusPageUrl: '<https://hostname:port/service-path/application/info>',
            healthCheckUrl: '<https://hostname:port/service-path/application/health>',
            dataCenterInfo: { '@class': 'com.netflix.appinfo.InstanceInfo$DefaultDataCenterInfo', name: 'MyOwn' },
        },
    },
    null,
    2
);
