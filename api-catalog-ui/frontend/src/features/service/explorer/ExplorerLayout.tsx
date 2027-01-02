/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { useContext, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import type { MouseEvent as ReactMouseEvent } from 'react';
import InstanceInfo from '../InstanceInfo';
import { ExplorerViewContext } from './ExplorerViewContext';
import type { ExplorerSystem, SwaggerInfo, SwaggerSystemProps } from './explorerSystem';
import { immutableGetIn, plain } from './explorerSystem';
import ExplorerOperationDetail from './ExplorerOperationDetail';
import ExplorerSchemaDetail from './ExplorerSchemaDetail';
import ExplorerTrySheet from './ExplorerTrySheet';
import { operationReferencesSchema } from './explorerDetail';
import {
    availableMethods,
    collectOperations,
    collectSchemas,
    filterOperations,
    groupOperations,
    operationLabel,
} from './explorerOperations';
import type { ExplorerOperation } from './explorerOperations';
import '../explorer.css';

/** Explorer width below which the layout is the narrow one-pane layout (explorer.css). */
const NARROW_EXPLORER_WIDTH = 850;

/** True when the Explorer root is at the narrow one-pane width the container query picks. */
function isNarrowWidth(node: HTMLElement | null): boolean {
    return node !== null && node.clientWidth <= NARROW_EXPLORER_WIDTH;
}

/** True when the key event comes from a field the user types in (E5 / keyboard shortcuts). */
function isFormField(target: EventTarget | null): boolean {
    if (target === null || target === undefined) {
        return false;
    }
    const element = target as Partial<HTMLElement>;
    if (typeof element.tagName !== 'string') {
        return false;
    }
    if (element.tagName === 'INPUT' || element.tagName === 'TEXTAREA' || element.tagName === 'SELECT') {
        return true;
    }
    return element.isContentEditable === true;
}

function readText(info: SwaggerInfo | undefined, field: string): string {
    if (info === undefined || info === null || typeof info.get !== 'function') {
        return '';
    }
    const value = info.get(field);
    return typeof value === 'string' ? value : '';
}

/**
 * OpenAPI Explorer layout (E1-E5, E10): the Swagger UI layout registered by the Explorer plugin.
 * Swagger UI's own system supplies the spec selectors, the resolved operation subtree and the
 * components the header renders; this layout arranges them: header with the API version chip and
 * the "API details" disclosure, the navigation column (Operations / Schemas, search, method
 * filter) and the operation detail. Two columns when the Explorer is at least 851px wide, list
 * then detail below (explorer.css, container queries). The selected operation is state above the
 * Explorer (the URL).
 */
export default function ExplorerLayout(props: SwaggerSystemProps) {
    const view = useContext(ExplorerViewContext);
    const {
        specSelectors,
        specActions,
        getComponent,
        authActions,
        authSelectors,
        getConfigs,
        layoutActions,
        layoutSelectors,
        fn,
        Im,
    } = props;
    const [tab, setTab] = useState<'operations' | 'schemas'>('operations');
    const [phrase, setPhrase] = useState('');
    const [method, setMethod] = useState('');
    const [schemaPhrase, setSchemaPhrase] = useState('');
    const [selectedSchema, setSelectedSchema] = useState<string | null>(null);
    const [detailsOpen, setDetailsOpen] = useState(false);
    // Try it out side sheet (E6) of the selected operation; closing returns focus to its trigger.
    const [tryOpen, setTryOpen] = useState(false);
    const tryReturnFocusRef = useRef(false);
    // Back returns to the list at once: the URL change that clears `?op=` is a router transition,
    // and the list must not wait for it.
    const [backPending, setBackPending] = useState(false);
    // Bumped by every selection the user makes, so the detail heading takes focus even when the
    // selected operation itself did not change (the first row opening the default operation).
    const [focusRequest, setFocusRequest] = useState(0);
    // True from a user selection until the detail pane consumes it. A detail that mounts for any
    // other reason (filtering through zero results, browser Back, the default selection) must never
    // take focus, even after an earlier selection.
    const pendingFocusRef = useRef(false);

    const specJson = typeof specSelectors.specJson === 'function' ? specSelectors.specJson() : undefined;
    // Swagger UI writes the document into its store once more right after mounting; a resolved
    // subtree requested before that write is discarded as stale. Remounting the detail pane when
    // the store document changes gives the selected operation a request that can complete.
    const [specRevision, setSpecRevision] = useState(0);
    const previousSpecJson = useRef(specJson);
    useEffect(() => {
        if (previousSpecJson.current !== specJson) {
            previousSpecJson.current = specJson;
            setSpecRevision((revision) => revision + 1);
        }
    }, [specJson]);
    const info = typeof specSelectors.info === 'function' ? specSelectors.info() : undefined;
    const title = readText(info, 'title');
    const version = readText(info, 'version');
    const description = readText(info, 'description');

    const operations = useMemo<ExplorerOperation[]>(
        () =>
            collectOperations(
                typeof specSelectors.taggedOperations === 'function' ? specSelectors.taggedOperations() : undefined,
                specJson
            ),
        [specSelectors, specJson]
    );
    const schemas = useMemo(() => collectSchemas(specJson), [specJson]);
    const visibleSchemas = useMemo(() => {
        const needle = schemaPhrase.trim().toLowerCase();
        return needle === '' ? schemas : schemas.filter((name) => name.toLowerCase().includes(needle));
    }, [schemas, schemaPhrase]);
    // The schema the detail pane shows; a document that no longer declares it shows the hint again.
    const activeSchema = selectedSchema !== null && schemas.includes(selectedSchema) ? selectedSchema : null;
    const schemaBasePath = useMemo(() => {
        const components = immutableGetIn(specJson, ['components', 'schemas']);
        return components !== undefined && components !== null ? ['components', 'schemas'] : ['definitions'];
    }, [specJson]);
    const activeSchemaValue =
        activeSchema === null ? undefined : immutableGetIn(specJson, [...schemaBasePath, activeSchema]);
    // The schema declarations "Used by" follows references through (definitions / components.schemas).
    const schemaDefinitions = useMemo(() => {
        const declarations = plain<Record<string, unknown>>(immutableGetIn(specJson, schemaBasePath));
        return declarations !== null && declarations !== undefined && typeof declarations === 'object'
            ? declarations
            : undefined;
    }, [specJson, schemaBasePath]);
    const schemaUsedBy = useMemo(
        () =>
            activeSchema === null
                ? []
                : operations.filter((operation) =>
                      operationReferencesSchema(operation.document, activeSchema, schemaDefinitions)
                  ),
        [operations, activeSchema, schemaDefinitions]
    );
    const methods = useMemo(() => availableMethods(operations), [operations]);
    const filtered = useMemo(() => filterOperations(operations, { phrase, method }), [operations, phrase, method]);
    const groups = useMemo(() => groupOperations(filtered), [filtered]);

    const requestedKey = view?.operationKey ?? null;
    const explicit =
        !backPending && requestedKey !== null && operations.some((operation) => operation.key === requestedKey);
    const selected: ExplorerOperation | null = explicit
        ? (operations.find((operation) => operation.key === requestedKey) ?? null)
        : (filtered[0] ?? null);
    const selectedKey = selected?.key ?? null;
    const hasOperation = explicit;

    // The sheet belongs to the selected operation: a new selection (or a filter that removes it)
    // closes it, and closing returns focus to the operation's own Try it out trigger.
    const previousSheetKey = useRef<string | null>(selectedKey);
    const rootRef = useRef<HTMLDivElement>(null);
    useEffect(() => {
        if (previousSheetKey.current !== selectedKey) {
            previousSheetKey.current = selectedKey;
            setTryOpen(false);
        }
    }, [selectedKey]);

    useEffect(() => {
        if (tryOpen || !tryReturnFocusRef.current) {
            return;
        }
        tryReturnFocusRef.current = false;
        const trigger = rootRef.current?.querySelector<HTMLElement>('[data-testid="explorer-try"]');
        trigger?.focus();
    }, [tryOpen]);

    const closeTrySheet = () => {
        tryReturnFocusRef.current = true;
        setTryOpen(false);
    };
    // The narrow layout shows one pane: the list, or the detail of the selected operation / schema.
    const detailOpen = tab === 'schemas' ? activeSchema !== null : hasOperation;

    // Previous / Next walk the filtered list (E5); an operation the filter hides has no position.
    const selectedIndex = selected === null ? -1 : filtered.findIndex((operation) => operation.key === selected.key);
    const previous = selectedIndex > 0 ? filtered[selectedIndex - 1] : null;
    const next = selectedIndex >= 0 && selectedIndex < filtered.length - 1 ? filtered[selectedIndex + 1] : null;

    // Swagger UI resolves an operation's subtree lazily and drops a resolution whose document
    // changed under it (it stores the document once more right after mounting). When the selected
    // operation is still unresolved, ask for it through Swagger UI's own `requestResolvedSubtree`,
    // so the detail pane does not stay empty.
    const selectedSpecPath = selected?.specPath ?? null;
    const selectedPath = useMemo<unknown[] | null>(() => {
        if (selected === null) {
            return null;
        }
        if (
            selectedSpecPath !== null &&
            typeof selectedSpecPath === 'object' &&
            typeof (selectedSpecPath as { toJS?: unknown }).toJS === 'function'
        ) {
            return (selectedSpecPath as { toJS: () => unknown[] }).toJS();
        }
        return ['paths', selected.path, selected.method];
    }, [selected, selectedSpecPath]);
    const resolvedSubtree = selectedPath === null ? undefined : specSelectors.specResolvedSubtree?.(selectedPath);

    useEffect(() => {
        const request = specActions?.requestResolvedSubtree;
        if (selectedPath === null || request === undefined) {
            return undefined;
        }
        const check = () => {
            const resolved = specSelectors.specResolvedSubtree?.(selectedPath);
            if (resolved === undefined || resolved === null) {
                request(selectedPath);
            }
        };
        check();
        const timers = [setTimeout(check, 250), setTimeout(check, 1000)];
        return () => {
            timers.forEach((timer) => clearTimeout(timer));
        };
    }, [selectedPath, specRevision, specActions, specSelectors]);

    const detailRef = useRef<HTMLElement>(null);
    const searchRef = useRef<HTMLInputElement>(null);
    const schemaSearchRef = useRef<HTMLInputElement>(null);
    const navRef = useRef<HTMLElement>(null);
    const rowRefs = useRef<Map<string, HTMLButtonElement>>(new Map());
    const restoreRef = useRef<{ id: string; scrollTop: number } | null>(null);
    const previousKeyRef = useRef<string | null>(requestedKey);

    useEffect(() => {
        setBackPending(false);
        const previousRequested = previousKeyRef.current;
        previousKeyRef.current = requestedKey;
        if (requestedKey === null && previousRequested !== null && restoreRef.current !== null) {
            const restore = restoreRef.current;
            restoreRef.current = null;
            if (navRef.current) {
                navRef.current.scrollTop = restore.scrollTop;
            }
            rowRefs.current.get(restore.id)?.focus();
        }
    }, [requestedKey]);

    // The keyboard shortcuts follow the layout the container queries pick: Esc goes back to the list
    // only on the narrow one-pane layout. The width is measured in a layout effect, so the first
    // paint already carries the measured layout (`explorer-narrow`) instead of the unmeasured
    // default, and the Escape shortcut itself reads the live width (below) rather than only this
    // state: a key pressed before the measurement update commits must not be judged against a
    // layout the Explorer does not have.
    const [narrow, setNarrow] = useState(false);
    useLayoutEffect(() => {
        const node = rootRef.current;
        if (node === null) {
            return undefined;
        }
        const measure = () => setNarrow(isNarrowWidth(node));
        measure();
        if (typeof ResizeObserver === 'undefined') {
            return undefined;
        }
        const observer = new ResizeObserver(measure);
        observer.observe(node);
        return () => observer.disconnect();
    }, []);

    const backFromDetail = () => {
        if (tab === 'schemas') {
            setSelectedSchema(null);
            return;
        }
        if (selectedKey !== null) {
            restoreRef.current = { id: selectedKey, scrollTop: navRef.current?.scrollTop ?? 0 };
        }
        setBackPending(true);
        view?.onOperationChange?.(null, { replace: true });
    };

    const firstFiltered = filtered[0] ?? null;

    const filtering = phrase.trim() !== '' || method !== '';
    const clearFilters = () => {
        setPhrase('');
        setMethod('');
    };

    const selectOperation = (operation: ExplorerOperation) => {
        // Only a key the URL already names is a no-op for the URL; the default first operation
        // still has to be recorded, so the narrow layout can open it and the URL keeps the
        // selection (E4). Every selection asks the detail heading for focus.
        if (operation.key !== requestedKey) {
            view?.onOperationChange?.(operation.key);
        }
        pendingFocusRef.current = true;
        setFocusRequest((request) => request + 1);
    };

    // The detail pane consumes the pending focus exactly once per user selection.
    const claimFocus = (): boolean => {
        if (!pendingFocusRef.current) {
            return false;
        }
        pendingFocusRef.current = false;
        return true;
    };

    const handleBack = (event: ReactMouseEvent<HTMLButtonElement>) => {
        event.preventDefault();
        backFromDetail();
    };

    const registerRow = (key: string) => (element: HTMLButtonElement | null) => {
        if (element === null) {
            rowRefs.current.delete(key);
        } else {
            rowRefs.current.set(key, element);
        }
    };

    // Keyboard shortcuts (E5): `/` focuses the search of the active tab, Enter in the operations
    // search opens its first result, the arrow keys walk the filtered list, Esc goes back on the
    // narrow layout. No dependency array: the listener closes over the current selection and filter.
    useEffect(() => {
        const onKeyDown = (event: KeyboardEvent) => {
            if (event.defaultPrevented || event.altKey || event.ctrlKey || event.metaKey) {
                return;
            }
            // The Try it out sheet is modal: it owns its keyboard (focus trap, Esc closes it).
            if (tryOpen) {
                return;
            }
            const typing = isFormField(event.target);
            if (event.key === '/') {
                if (typing) {
                    return;
                }
                const search = tab === 'schemas' ? schemaSearchRef.current : searchRef.current;
                if (search === null) {
                    return;
                }
                event.preventDefault();
                search.focus();
                return;
            }
            if (event.key === 'Escape') {
                // The layout is the one the container query picks from the live width; the measured
                // `narrow` state is only the fallback for a root that is not attached yet.
                const narrowLayout = rootRef.current === null ? narrow : isNarrowWidth(rootRef.current);
                // A dialog (Swagger UI's auth dialog) owns Escape while it is open.
                if (
                    !narrowLayout ||
                    !detailOpen ||
                    authSelectors?.shownDefinitions?.() ||
                    document.querySelector('[role="dialog"]') !== null
                ) {
                    return;
                }
                event.preventDefault();
                backFromDetail();
                return;
            }
            if (typing || tab !== 'operations') {
                return;
            }
            if (event.key === 'ArrowLeft' && previous !== null) {
                event.preventDefault();
                selectOperation(previous);
            } else if (event.key === 'ArrowRight' && next !== null) {
                event.preventDefault();
                selectOperation(next);
            }
        };
        document.addEventListener('keydown', onKeyDown);
        return () => document.removeEventListener('keydown', onKeyDown);
    });

    const Markdown = typeof getComponent === 'function' ? getComponent('Markdown', true) : null;
    const ServersContainer = typeof getComponent === 'function' ? getComponent('ServersContainer', true) : null;
    const SchemesContainer = typeof getComponent === 'function' ? getComponent('SchemesContainer', true) : null;
    const AuthorizeBtnContainer =
        typeof getComponent === 'function' ? getComponent('AuthorizeBtnContainer', true) : null;

    const servers = typeof specSelectors.servers === 'function' ? specSelectors.servers() : undefined;
    const schemes = typeof specSelectors.schemes === 'function' ? specSelectors.schemes() : undefined;
    const hasServers = Boolean(servers && servers.size);
    const hasSchemes = Boolean(schemes && schemes.size);
    const hasSecurityDefinitions =
        typeof specSelectors.securityDefinitions === 'function' && Boolean(specSelectors.securityDefinitions());

    const heading = title !== '' ? title : (view?.service.title ?? 'API documentation');

    // The operation detail's "Details" button opens Swagger UI's own auth dialog: the dialog is
    // rendered by the Authorize button inside the API details disclosure, so the disclosure opens
    // with it.
    const openAuthDialog = () => {
        setDetailsOpen(true);
        const definitions = authSelectors?.definitionsToAuthorize?.();
        authActions?.showDefinitions?.(definitions);
    };

    const system: ExplorerSystem = {
        specSelectors,
        specActions,
        getComponent,
        authActions,
        authSelectors,
        getConfigs,
        layoutActions,
        layoutSelectors,
        fn,
        Im,
    };

    return (
        <div
            className={`swagger-ui explorer${detailOpen ? ' explorer-has-op' : ''}${narrow ? ' explorer-narrow' : ''}`}
            data-testid="explorer"
            ref={rootRef}
        >
            <header className="explorer-header">
                <h3 className="explorer-title" data-testid="explorer-title">
                    {heading}
                </h3>
                {version !== '' && (
                    <span className="explorer-chip explorer-version-chip" data-testid="explorer-version">
                        {version}
                    </span>
                )}
                {view !== null && view !== undefined && view.format !== '' && (
                    <span className="explorer-chip explorer-format-chip" data-testid="explorer-format">
                        {view.format}
                    </span>
                )}
                <button
                    type="button"
                    className="explorer-details-toggle"
                    data-testid="explorer-api-details"
                    aria-expanded={detailsOpen}
                    aria-controls="explorer-api-details-panel"
                    onClick={() => setDetailsOpen((open) => !open)}
                >
                    API details
                </button>
                <div className="explorer-details" id="explorer-api-details-panel" hidden={!detailsOpen}>
                    {description !== '' && Markdown !== null && (
                        <div className="explorer-description" data-testid="explorer-description">
                            <Markdown source={description} />
                        </div>
                    )}
                    {view !== null && view !== undefined && (
                        <InstanceInfo service={view.service} tiles={view.tiles} selectedVersion={view.apiKey} />
                    )}
                    {hasServers && ServersContainer !== null && (
                        <div className="explorer-servers" data-testid="explorer-servers">
                            <ServersContainer />
                        </div>
                    )}
                    {hasSchemes && SchemesContainer !== null && (
                        <div className="explorer-servers" data-testid="explorer-schemes">
                            <SchemesContainer />
                        </div>
                    )}
                    {hasSecurityDefinitions && AuthorizeBtnContainer !== null && (
                        <div className="explorer-authorize" data-testid="explorer-authorize">
                            <AuthorizeBtnContainer />
                        </div>
                    )}
                    <dl className="explorer-shortcuts" data-testid="explorer-shortcuts">
                        <div className="explorer-shortcut">
                            <dt>
                                <kbd>/</kbd>
                            </dt>
                            <dd>Focus the search</dd>
                        </div>
                        <div className="explorer-shortcut">
                            <dt>
                                <kbd>Enter</kbd>
                            </dt>
                            <dd>Open the first operation of the list</dd>
                        </div>
                        <div className="explorer-shortcut">
                            <dt>
                                <kbd>←</kbd> <kbd>→</kbd>
                            </dt>
                            <dd>Previous and next operation</dd>
                        </div>
                        <div className="explorer-shortcut">
                            <dt>
                                <kbd>Esc</kbd>
                            </dt>
                            <dd>Back to the list (narrow layout)</dd>
                        </div>
                    </dl>
                </div>
            </header>
            <div className="explorer-body">
                <nav className="explorer-nav" data-testid="explorer-nav" aria-label="API documentation" ref={navRef}>
                    <div className="explorer-tabs" role="tablist" aria-label="Documentation sections">
                        <button
                            type="button"
                            role="tab"
                            id="explorer-tab-operations"
                            className="explorer-tab"
                            aria-selected={tab === 'operations'}
                            aria-controls="explorer-panel-operations"
                            data-testid="explorer-operations-tab"
                            onClick={() => {
                                setTab('operations');
                                setFocusRequest(0);
                            }}
                        >
                            {`Operations (${filtered.length})`}
                        </button>
                        <button
                            type="button"
                            role="tab"
                            id="explorer-tab-schemas"
                            className="explorer-tab"
                            aria-selected={tab === 'schemas'}
                            aria-controls="explorer-panel-schemas"
                            data-testid="explorer-schemas-tab"
                            onClick={() => {
                                setTab('schemas');
                                setFocusRequest(0);
                            }}
                        >
                            {`Schemas (${schemas.length})`}
                        </button>
                    </div>
                    {tab === 'operations' && (
                        <div
                            id="explorer-panel-operations"
                            className="explorer-panel"
                            role="tabpanel"
                            aria-labelledby="explorer-tab-operations"
                        >
                            <div className="explorer-filters">
                                <div className="explorer-search-field">
                                    <input
                                        id="explorer-search"
                                        ref={searchRef}
                                        type="search"
                                        className="explorer-search"
                                        data-testid="explorer-search"
                                        placeholder="Find operation"
                                        aria-label="Find operation"
                                        value={phrase}
                                        onChange={(event) => setPhrase(event.target.value)}
                                        onKeyDown={(event) => {
                                            if (event.key === 'Enter' && firstFiltered !== null) {
                                                event.preventDefault();
                                                selectOperation(firstFiltered);
                                            }
                                        }}
                                    />
                                    <kbd className="explorer-search-hint" aria-hidden="true">
                                        /
                                    </kbd>
                                </div>
                                <select
                                    className="explorer-method-filter"
                                    data-testid="explorer-method-filter"
                                    aria-label="HTTP method"
                                    value={method}
                                    onChange={(event) => setMethod(event.target.value)}
                                >
                                    <option value="">All methods</option>
                                    {methods.map((entry) => (
                                        <option key={entry} value={entry}>
                                            {entry.toUpperCase()}
                                        </option>
                                    ))}
                                </select>
                            </div>
                            {filtering && (
                                <div className="explorer-result" data-testid="explorer-result" role="status">
                                    <span>
                                        {filtered.length === 1
                                            ? '1 operation matches'
                                            : `${filtered.length} operations match`}
                                    </span>
                                    <button
                                        type="button"
                                        className="explorer-clear"
                                        data-testid="explorer-clear-filters"
                                        onClick={clearFilters}
                                    >
                                        Clear filters
                                    </button>
                                </div>
                            )}
                            {filtered.length === 0 ? (
                                <div className="explorer-empty" data-testid="explorer-empty">
                                    <p className="explorer-empty-text">No operation matches the current filter.</p>
                                    <button type="button" className="explorer-clear" onClick={clearFilters}>
                                        Clear filters
                                    </button>
                                </div>
                            ) : (
                                <ul className="explorer-list">
                                    {groups.map((group) => (
                                        <li key={group.tag} className="explorer-group">
                                            <h4 className="explorer-group-title">{group.tag}</h4>
                                            <ul className="explorer-group-operations">
                                                {group.operations.map((operation) => (
                                                    <li key={operation.key}>
                                                        <button
                                                            type="button"
                                                            ref={registerRow(operation.key)}
                                                            className={`explorer-operation${
                                                                selectedKey === operation.key ? ' is-selected' : ''
                                                            }`}
                                                            data-testid="explorer-operation"
                                                            data-operation-id={operation.key}
                                                            aria-current={
                                                                selectedKey === operation.key ? 'true' : undefined
                                                            }
                                                            onClick={() => selectOperation(operation)}
                                                        >
                                                            <span
                                                                className={`explorer-method explorer-method-${operation.method}`}
                                                            >
                                                                {operation.method.toUpperCase()}
                                                            </span>
                                                            <span className="explorer-operation-text">
                                                                <span className="explorer-operation-summary">
                                                                    {operationLabel(operation)}
                                                                </span>
                                                                <code className="explorer-operation-path">
                                                                    {operation.path}
                                                                </code>
                                                            </span>
                                                        </button>
                                                    </li>
                                                ))}
                                            </ul>
                                        </li>
                                    ))}
                                </ul>
                            )}
                        </div>
                    )}
                    {tab === 'schemas' && (
                        <div
                            id="explorer-panel-schemas"
                            className="explorer-panel"
                            role="tabpanel"
                            aria-labelledby="explorer-tab-schemas"
                        >
                            {schemas.length === 0 ? (
                                <p className="explorer-empty-text">This document declares no schemas.</p>
                            ) : (
                                <>
                                    <div className="explorer-filters">
                                        <div className="explorer-search-field">
                                            <input
                                                id="explorer-schema-search"
                                                ref={schemaSearchRef}
                                                type="search"
                                                className="explorer-search"
                                                data-testid="explorer-schema-search"
                                                placeholder="Find schema"
                                                aria-label="Find schema"
                                                value={schemaPhrase}
                                                onChange={(event) => setSchemaPhrase(event.target.value)}
                                            />
                                        </div>
                                    </div>
                                    {visibleSchemas.length === 0 ? (
                                        <div className="explorer-empty" data-testid="explorer-schema-empty">
                                            <p className="explorer-empty-text">No schema matches the current filter.</p>
                                            <button
                                                type="button"
                                                className="explorer-clear"
                                                onClick={() => setSchemaPhrase('')}
                                            >
                                                Clear filters
                                            </button>
                                        </div>
                                    ) : (
                                        <ul className="explorer-schema-list">
                                            {visibleSchemas.map((name) => (
                                                <li key={name}>
                                                    <button
                                                        type="button"
                                                        className={`explorer-schema${
                                                            activeSchema === name ? ' is-selected' : ''
                                                        }`}
                                                        data-testid="explorer-schema"
                                                        data-schema-name={name}
                                                        aria-current={activeSchema === name ? 'true' : undefined}
                                                        onClick={() => setSelectedSchema(name)}
                                                    >
                                                        {name}
                                                    </button>
                                                </li>
                                            ))}
                                        </ul>
                                    )}
                                </>
                            )}
                        </div>
                    )}
                </nav>
                <section
                    className="explorer-detail"
                    data-testid="explorer-detail"
                    aria-label="Operation detail"
                    tabIndex={-1}
                    ref={detailRef}
                >
                    <button type="button" className="explorer-back" data-testid="explorer-back" onClick={handleBack}>
                        <span aria-hidden="true">← </span>
                        {tab === 'schemas' ? 'Back to schemas' : 'Back to operations'}
                    </button>
                    {tab === 'schemas' && activeSchema !== null && activeSchemaValue !== undefined && (
                        <ExplorerSchemaDetail
                            name={activeSchema}
                            schema={activeSchemaValue}
                            specPath={[...schemaBasePath, activeSchema]}
                            system={system}
                            usedBy={schemaUsedBy}
                            onSelect={(operation) => {
                                setTab('operations');
                                selectOperation(operation);
                            }}
                        />
                    )}
                    {tab === 'schemas' && activeSchema === null && (
                        <p className="explorer-empty-text" data-testid="explorer-schema-hint">
                            Select a schema to see its model and the operations that use it.
                        </p>
                    )}
                    {tab === 'operations' && selected !== null && (
                        <ExplorerOperationDetail
                            operation={selected}
                            resolved={resolvedSubtree}
                            system={system}
                            open={hasOperation}
                            visible={!narrow || detailOpen}
                            focusRequest={focusRequest}
                            claimFocus={claimFocus}
                            pager={{
                                previous,
                                next,
                                index: selectedIndex,
                                total: filtered.length,
                                filtering,
                            }}
                            onSelect={selectOperation}
                            onClearFilters={clearFilters}
                            onOpenAuth={openAuthDialog}
                            onOpenTryItOut={() => setTryOpen(true)}
                        />
                    )}
                </section>
            </div>
            {tryOpen && selected !== null && (
                <ExplorerTrySheet
                    operation={selected}
                    resolved={resolvedSubtree}
                    system={system}
                    onClose={closeTrySheet}
                />
            )}
        </div>
    );
}
