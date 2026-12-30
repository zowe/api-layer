/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { createRoot } from 'react-dom/client';
import { Provider } from 'react-redux';
import { applyMiddleware, compose, createStore } from 'redux';
import logger from 'redux-logger';
import { HashRouter } from 'react-router';
import { PersistGate } from 'redux-persist/integration/react';
import { createBlacklistFilter } from 'redux-persist-transform-filter';

import storageSession from 'redux-persist/lib/storage/session';
import { persistReducer, persistStore } from 'redux-persist';
import { thunk } from 'redux-thunk';
import { rootReducer } from './reducers/index';
import Spinner from './components/Spinner/Spinner';
import { AppProviders } from './app/AppProviders';
import { AppShell } from './app/AppShell';

import('./index.css');

// do not save authentication errors
const authenticationReducerBlacklistFilter = createBlacklistFilter('authenticationReducer', ['error']);

const persistConfig = {
    key: 'root',
    storage: storageSession,
    transforms: [authenticationReducerBlacklistFilter],
};

const composeEnhancers = compose;
const middlewares = [thunk];
if (typeof process !== 'undefined' && process?.env?.NODE_ENV !== 'production') {
    middlewares.push(logger);
}
const persistedReducer = persistReducer(persistConfig, rootReducer);
const store = createStore(persistedReducer, composeEnhancers(applyMiddleware(...middlewares)));
const persistor = persistStore(store);

const container = document.getElementById('root');

createRoot(container).render(
    <AppProviders>
        <HashRouter>
            <Provider store={store}>
                <PersistGate loading={<Spinner isLoading />} persistor={persistor}>
                    <AppShell />
                </PersistGate>
            </Provider>
        </HashRouter>
    </AppProviders>
);
