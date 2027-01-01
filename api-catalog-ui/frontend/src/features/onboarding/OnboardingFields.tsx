/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { useEffect, useState } from 'react';
import type { ReactNode } from 'react';
import type { CategoryConfig, FieldConfig, FieldValue, OnboardingMethod } from './methods';
import {
    API_CATEGORY,
    AUTHENTICATION_CATEGORY,
    authSchemeDescription,
    gatewayPathChoices,
    isApiGatewayLinked,
    isWideField,
    presentationOf,
    ROUTES_CATEGORY,
} from './presentation';
import { touchedFieldKey, visibleFields } from './wizardState';
import type { FieldIssue, WizardAction } from './wizardState';
import type { SetValues } from './yamlOutput';

export function slug(value: string): string {
    return value
        .toLowerCase()
        .replace(/[^a-z0-9]+/g, '-')
        .replace(/^-+|-+$/g, '');
}

/** DOM id of a field control; the page uses it to move focus to a field it just added. */
export function fieldId(categoryText: string, setIndex: number, fieldKey: string): string {
    return `onboarding-${slug(categoryText)}-${setIndex}-${slug(fieldKey)}`;
}

export function addButtonId(categoryText: string): string {
    return `onboarding-add-${slug(categoryText)}`;
}

/** What every part of the form needs from the page. */
export interface FormContext {
    sets: Record<string, SetValues[]>;
    touched: Record<string, boolean>;
    /** True once Continue was attempted on this step: every problem shows, not only touched ones. */
    showAllErrors: boolean;
    issues: FieldIssue[];
    dispatch: (action: WizardAction) => void;
    /** Move focus to the element with this id after the next render. */
    requestFocus: (id: string) => void;
}

interface FieldRowProps {
    category: CategoryConfig;
    field: FieldConfig;
    setIndex: number;
    values: SetValues;
    context: FormContext;
    /** Replaces the configured options (the gateway paths an API can use). */
    choices?: string[];
}

function FieldRow({ category, field, setIndex, values, context, choices }: FieldRowProps) {
    const id = fieldId(category.text, setIndex, field.key);
    const issue = context.issues.find(
        (entry) => entry.category === category.text && entry.field === field.key && entry.setIndex === setIndex
    );
    const showError =
        issue !== undefined &&
        (context.showAllErrors || context.touched[touchedFieldKey(category.text, setIndex, field.key)] === true);
    const describedBy = [field.tooltip === undefined ? '' : `${id}-help`, showError ? `${id}-error` : '']
        .filter((part) => part !== '')
        .join(' ');
    const value = String(values[field.key] ?? field.value);
    const options = choices ?? field.options;
    const onChange = (next: FieldValue) =>
        context.dispatch({ type: 'edit-field', category: category.text, setIndex, field: field.key, value: next });
    const shared = {
        id,
        'aria-invalid': showError,
        'aria-describedby': describedBy === '' ? undefined : describedBy,
    };

    let control: ReactNode;
    if (options !== undefined) {
        control = (
            <select {...shared} value={value} onChange={(event) => onChange(event.target.value)}>
                {options.map((option) => (
                    <option key={option} value={option}>
                        {option === '' ? 'Choose…' : option}
                    </option>
                ))}
            </select>
        );
    } else if (field.type === 'textarea') {
        control = <textarea {...shared} rows={3} value={value} onChange={(event) => onChange(event.target.value)} />;
    } else {
        control = (
            <input
                {...shared}
                type={field.type === 'password' ? 'password' : 'text'}
                value={value}
                maxLength={field.maxLength}
                spellCheck={false}
                autoComplete="off"
                onChange={(event) => onChange(event.target.value)}
            />
        );
    }

    const classes = ['onboarding-field'];
    if (isWideField(category.text, field.key)) {
        classes.push('onboarding-field-wide');
    }
    return (
        <div className={classes.join(' ')} data-testid={`field-${slug(category.text)}-${setIndex}-${slug(field.key)}`}>
            <label htmlFor={id}>{field.question}</label>
            {control}
            {field.tooltip !== undefined && (
                <p id={`${id}-help`} className="onboarding-hint">
                    {field.tooltip}
                </p>
            )}
            {showError && (
                <p id={`${id}-error`} className="onboarding-field-error">
                    {issue?.message}
                </p>
            )}
        </div>
    );
}

interface OptionalGroupProps {
    title: string;
    /** Opens the disclosure: it holds a value or a problem the user needs to see. */
    needed: boolean;
    children: ReactNode;
}

function OptionalGroup({ title, needed, children }: OptionalGroupProps) {
    const [open, setOpen] = useState(needed);
    useEffect(() => {
        if (needed) {
            setOpen(true);
        }
    }, [needed]);
    return (
        <details
            className="onboarding-optional"
            open={open}
            onToggle={(event) => setOpen((event.currentTarget as HTMLDetailsElement).open)}
        >
            <summary>
                <span>{title}</span>
                <span className="onboarding-optional-tag">Optional</span>
            </summary>
            <div className="onboarding-fields">{children}</div>
        </details>
    );
}

interface SetFieldsProps {
    category: CategoryConfig;
    setIndex: number;
    context: FormContext;
    /** Fields the form does not show for this set. */
    hidden?: string[];
    choices?: Record<string, string[]>;
}

function SetFields({ category, setIndex, context, hidden = [], choices = {} }: SetFieldsProps) {
    const values = context.sets[category.text]?.[setIndex] ?? {};
    const fields = visibleFields(category, values).filter((field) => !hidden.includes(field.key));
    const { optionalTitle } = presentationOf(category.text);
    const folded = optionalTitle === undefined ? [] : fields.filter((field) => field.optional === true);
    const shown = fields.filter((field) => !folded.includes(field));
    const row = (field: FieldConfig) => (
        <FieldRow
            key={field.key}
            category={category}
            field={field}
            setIndex={setIndex}
            values={values}
            context={context}
            choices={choices[field.key]}
        />
    );
    const needed = folded.some(
        (field) =>
            String(values[field.key] ?? '') !== '' ||
            (context.showAllErrors &&
                context.issues.some(
                    (issue) =>
                        issue.category === category.text && issue.setIndex === setIndex && issue.field === field.key
                ))
    );
    return (
        <>
            {shown.length > 0 && <div className="onboarding-fields">{shown.map(row)}</div>}
            {folded.length > 0 && optionalTitle !== undefined && (
                <OptionalGroup title={optionalTitle} needed={needed}>
                    {folded.map(row)}
                </OptionalGroup>
            )}
        </>
    );
}

interface RemoveButtonProps {
    label: string;
    onRemove: () => void;
}

function RemoveButton({ label, onRemove }: RemoveButtonProps) {
    return (
        <button
            type="button"
            className="onboarding-button-link onboarding-remove"
            aria-label={label}
            onClick={onRemove}
        >
            Remove
        </button>
    );
}

interface AddButtonProps {
    id: string;
    label: string;
    onAdd: () => void;
}

function AddButton({ id, label, onAdd }: AddButtonProps) {
    return (
        <button type="button" id={id} className="onboarding-button-link onboarding-add" onClick={onAdd}>
            <span aria-hidden="true">+</span> {label}
        </button>
    );
}

interface CategorySectionProps {
    category: CategoryConfig;
    context: FormContext;
}

/** A category of the service step: plain fields, or numbered items the user can add and remove. */
export function CategorySection({ category, context }: CategorySectionProps) {
    const { heading, itemLabel = category.text } = presentationOf(category.text);
    const sets = context.sets[category.text] ?? [{}];
    const headingId = `onboarding-category-${slug(category.text)}`;
    const item = itemLabel.toLowerCase();
    const add = () => {
        context.dispatch({ type: 'add-set', category: category.text });
        const firstField = Object.keys(category.template)[0];
        context.requestFocus(fieldId(category.text, sets.length, firstField));
    };
    const remove = (setIndex: number) => {
        context.dispatch({ type: 'remove-set', category: category.text, setIndex });
        context.requestFocus(addButtonId(category.text));
    };
    return (
        <section
            className="onboarding-section"
            aria-labelledby={heading === undefined ? undefined : headingId}
            data-testid={`category-${slug(category.text)}`}
        >
            {heading !== undefined && (
                <div className="onboarding-section-head">
                    <h3 id={headingId}>{heading}</h3>
                    {category.multiple && (
                        <AddButton id={addButtonId(category.text)} label={`Add ${item}`} onAdd={add} />
                    )}
                </div>
            )}
            {category.multiple ? (
                sets.map((_, setIndex) => (
                    // eslint-disable-next-line react/no-array-index-key -- a repeated item is identified by its position in the wizard state
                    <fieldset className="onboarding-set" key={`${category.text}-${setIndex}`}>
                        <legend className={sets.length === 1 ? 'onboarding-visually-hidden' : undefined}>
                            {`${itemLabel} ${setIndex + 1}`}
                        </legend>
                        {setIndex > 0 && (
                            <RemoveButton label={`Remove ${item} ${setIndex + 1}`} onRemove={() => remove(setIndex)} />
                        )}
                        <SetFields category={category} setIndex={setIndex} context={context} />
                    </fieldset>
                ))
            ) : (
                <SetFields category={category} setIndex={0} context={context} />
            )}
        </section>
    );
}

interface RoutesSectionProps {
    method: OnboardingMethod;
    context: FormContext;
}

/**
 * Routes with their APIs: the API at index `i` belongs to route `i`, so each route item holds the
 * API it exposes and the API gateway path follows the route. APIs beyond the number of routes (from
 * an imported file) keep their own item and choose one of the route gateway paths.
 */
export function RoutesSection({ method, context }: RoutesSectionProps) {
    const routes = method.categories.find((category) => category.text === ROUTES_CATEGORY);
    const apis = method.categories.find((category) => category.text === API_CATEGORY);
    if (routes === undefined || apis === undefined) {
        return null;
    }
    const routeSets = context.sets[ROUTES_CATEGORY] ?? [];
    const apiSets = context.sets[API_CATEGORY] ?? [];
    const addRouteId = addButtonId(ROUTES_CATEGORY);
    const apiFields = (setIndex: number) => {
        const linked = isApiGatewayLinked(context.sets, setIndex);
        const current = String(apiSets[setIndex]?.gatewayUrl ?? '');
        return (
            <SetFields
                category={apis}
                setIndex={setIndex}
                context={context}
                hidden={linked ? ['gatewayUrl'] : []}
                choices={linked ? {} : { gatewayUrl: gatewayPathChoices(context.sets, current) }}
            />
        );
    };
    const addRoute = () => {
        context.dispatch({ type: 'add-set', category: ROUTES_CATEGORY });
        context.requestFocus(fieldId(ROUTES_CATEGORY, routeSets.length, 'gatewayUrl'));
    };
    const addApiDetails = (setIndex: number) => {
        context.dispatch({ type: 'add-set', category: API_CATEGORY });
        context.dispatch({
            type: 'edit-field',
            category: API_CATEGORY,
            setIndex,
            field: 'gatewayUrl',
            value: routeSets[setIndex]?.gatewayUrl ?? '',
        });
        context.requestFocus(fieldId(API_CATEGORY, setIndex, 'apiId'));
    };
    const remove = (category: string, setIndex: number) => {
        context.dispatch({ type: 'remove-set', category, setIndex });
        context.requestFocus(addRouteId);
    };

    return (
        <section
            className="onboarding-section"
            aria-labelledby="onboarding-routes-heading"
            data-testid="routes-section"
        >
            <div className="onboarding-section-head">
                <h3 id="onboarding-routes-heading">Routes</h3>
                <AddButton id={addRouteId} label="Add route" onAdd={addRoute} />
            </div>
            <p className="onboarding-section-help">
                Each route exposes one API. The API uses the gateway path of its route.
            </p>
            {routeSets.map((_, setIndex) => (
                // eslint-disable-next-line react/no-array-index-key -- a route is identified by its position in the wizard state
                <fieldset className="onboarding-set onboarding-block" key={`route-${setIndex}`}>
                    <legend>{`Route ${setIndex + 1}`}</legend>
                    {setIndex > 0 && (
                        <RemoveButton
                            label={`Remove route ${setIndex + 1}`}
                            onRemove={() => remove(ROUTES_CATEGORY, setIndex)}
                        />
                    )}
                    <SetFields category={routes} setIndex={setIndex} context={context} />
                    {apiSets[setIndex] !== undefined && (
                        <div className="onboarding-subset">
                            <h4>API</h4>
                            {apiFields(setIndex)}
                        </div>
                    )}
                    {apiSets[setIndex] === undefined && setIndex === apiSets.length && (
                        <button
                            type="button"
                            className="onboarding-button-link onboarding-add"
                            onClick={() => addApiDetails(setIndex)}
                        >
                            <span aria-hidden="true">+</span> Add API details
                        </button>
                    )}
                </fieldset>
            ))}
            {apiSets.slice(routeSets.length).map((_, offset) => {
                const setIndex = routeSets.length + offset;
                return (
                    <fieldset className="onboarding-set onboarding-block" key={`api-${setIndex}`}>
                        <legend>{`API ${setIndex + 1}`}</legend>
                        <RemoveButton
                            label={`Remove API ${setIndex + 1}`}
                            onRemove={() => remove(API_CATEGORY, setIndex)}
                        />
                        {apiFields(setIndex)}
                    </fieldset>
                );
            })}
        </section>
    );
}

interface AuthenticationSectionProps {
    category: CategoryConfig;
    context: FormContext;
}

/** The scheme, what it means, then only the values that scheme needs. */
export function AuthenticationSection({ category, context }: AuthenticationSectionProps) {
    const values = context.sets[AUTHENTICATION_CATEGORY]?.[0] ?? {};
    const fields = visibleFields(category, values);
    const scheme = fields.find((field) => field.key === 'scheme');
    const dependent = fields.filter((field) => field.key !== 'scheme');
    const description = authSchemeDescription(String(values.scheme ?? ''));
    const row = (field: FieldConfig) => (
        <FieldRow key={field.key} category={category} field={field} setIndex={0} values={values} context={context} />
    );
    return (
        <section className="onboarding-section" data-testid={`category-${slug(category.text)}`}>
            {scheme !== undefined && <div className="onboarding-fields">{row(scheme)}</div>}
            {description !== '' && (
                <p className="onboarding-note" data-testid="auth-scheme-description">
                    {description}
                </p>
            )}
            {dependent.length > 0 && <div className="onboarding-fields">{dependent.map(row)}</div>}
            {category.helpUrl !== undefined && (
                <p className="onboarding-section-help">
                    <a href={category.helpUrl.link} target="_blank" rel="noreferrer">
                        {category.helpUrl.title}
                    </a>
                </p>
            )}
        </section>
    );
}
